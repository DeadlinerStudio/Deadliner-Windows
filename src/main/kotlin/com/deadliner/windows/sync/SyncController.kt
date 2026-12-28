package com.deadliner.windows.sync

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.deadliner.db.DeadlinerDatabase
import com.deadliner.sync.SyncTrigger
import com.deadliner.sync.WebDavChangeLogSyncOutcome
import com.deadliner.sync.transport.SyncBlobTransport
import com.deadliner.sync.webdav.WebDavCredentials
import com.deadliner.sync.webdav.WebDavTransportConfiguration
import com.deadliner.windows.app.SyncStatus
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.platform.CredentialStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import java.time.Duration
import java.time.Instant
import java.util.UUID

/** 一次同步的记录（Mac `SyncController.LogEntry`）：最新的在前，最多 [SyncController.LOG_LIMIT] 条，只在内存里（A69 a）。 */
data class LogEntry(
    val date: Instant,
    val succeeded: Boolean,
    /** 合并进本机的云端修改数。 */
    val applied: Int,
    /** 失败说明（已转成当前语言）；第一次临时错误是 [SyncController.transientMessage]（次要色，不是红色）。 */
    val message: String?,
    val id: UUID = UUID.randomUUID(),
)

/**
 * 同步的宿主层（Mac `SyncController`，`Sync/SyncController.swift`）。协议、合并、调度（写入后 0.4 秒、回到前台、前台每分钟、失败重试）
 * 都在 Core；这里只管配置、生命周期、睡眠与网络、后台定时，并记录结果。做法如下：
 *
 * - 结果去重与代数：gaps §1 C5（每次跑完 Core 回调两次；[PendingRequests]、[generation]）。[disable]、[stop] 都让代数加一，
 *   过期的回调、备份结果一律丢弃（N2、N4、G8）。
 * - [save] 的顺序照 Mac：先写凭据，再写设置，再查密码，最后才停掉旧配置（G6、G7、A37 a）。启用却没有密码时只抛错，
 *   状态和正在运行的配置都不动（Mac `save` :110-113）；后台间隔取当前已存的值，不取表单的（N3）；
 *   保存前把 scheme 改成小写，构造 Core 配置包 try/catch（C7）。
 * - 「后台同步」间隔只管后台计时器（Mac `restartBackgroundTimer`）。选「仅手动」时，Core 照样拿到真实的网络状态（本地修改 0.4 秒后上传），
 *   唤醒后在后台照样补一次，后台第一次临时错误照样 60 秒后重试（Mac `setForeground`、`didWake`、`record`）。
 * - 诊断日志只写类别，不写失败原文、地址、密码（N11）。
 *
 * 线程：Compose 状态只在 [scope]（EDT）上写；凭据、备份、检测在 [io] 上；Core 的回调里只做「转成普通数据 → [scope]」。
 * [stop] 例外：可能从关机钩子线程调用，不碰 Compose 状态（G8）。
 */
class SyncController(
    private val database: DeadlinerDatabase,
    private val settingsStore: SettingsStore,
    private val credentials: CredentialStore,
    private val ports: SyncPorts,
    /** 云端备份的目录（`<数据目录>/cloud-backups`）：用时再建，建不出来退回 `java.io.tmpdir`（G4）。 */
    private val cloudBackupDirectory: Path,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Instant = Instant::now,
    /** 唤醒后等多久再同步。 */
    private val wakeGrace: Duration = Duration.ofSeconds(30),
    /** 后台遇到第一次临时错误后多久重试（前台由 Core 重试）。 */
    private val transientRetry: Duration = Duration.ofSeconds(60),
    /** 合并了云端修改之后（EDT）：`AppModel::refreshAll`。 */
    private val didApplyRemoteChanges: () -> Unit,
) {
    /** 侧栏、设置卡片、同步页、托盘共用的状态。`internal set`：界面测试与截图直接设。 */
    var status: SyncStatus by mutableStateOf(SyncStatus.Disabled)
        internal set

    /** 已保存的设置（不是表单里正在改的）。 */
    var settings: SyncSettings by mutableStateOf(SyncSettings.load(settingsStore))
        internal set

    var log: List<LogEntry> by mutableStateOf(emptyList())
        internal set

    /** 最近一次启用同步前保存的云端备份（只在内存里）。 */
    var lastBackup: Path? by mutableStateOf(null)
        internal set

    /**
     * 已保存的地址 + 用户名有没有应用密码（Mac 每次重绘都读钥匙串；这里缓存成状态，[start]、[save]、[cancelPendingSync] 之后在 [io] 上重读）。
     * 决定密码框的占位文字，以及「检测服务器」能不能点（A38 a）。
     */
    var hasPassword: Boolean by mutableStateOf(false)
        internal set

    private val lifecycle = CoroutineScope(scope.coroutineContext + SupervisorJob(scope.coroutineContext[Job]))
    private val generation = AtomicLong()
    /** 每次 [commitSettings] 加一，含只抛错的那种：它已按新设置重读过 [hasPassword]，之前开始的读取不能再改（复审 stores-data/1）。 */
    private val commits = AtomicLong()
    /** [log] 和 [lastBackup] 属于哪个账号（规范化地址 + 用户名）：只有真的换成另一个账号时才清（复审 stores-data/0）。 */
    private var logAccount: Pair<String, String> = settings.normalizedURL to settings.username
    private val saveLock = Mutex()
    private var started = false
    @Volatile private var closed = false
    private var configured = false
    private var foreground = true
    private var suspended = false
    private var networkSubscription: AutoCloseable? = null
    private var powerSubscription: AutoCloseable? = null
    private var backupJob: Job? = null
    private var wakeJob: Job? = null
    private var retryJob: Job? = null
    private var timer: Job? = null
    // 恢复上次未完成的预检、主动保存和手动重试有不同的后台权限。延迟和 404 确认期间只保留来源，不保存密码。
    private enum class Preflight { RESTORE, SAVE, MANUAL }
    private var preflight: Preflight? = null

    /** Identity is per GET, even if a different window saves the same account again. */
    internal class Confirmation(val account: SyncSettings)
    internal var confirmation: Confirmation? by mutableStateOf(null)
        private set

    private var manualAfterWake = false
    private var transientFailures = 0
    private var pending: PendingRequests? = null

    @Synchronized
    fun start() {
        if (closed || started) return
        started = true
        networkSubscription = ports.network.subscribe { available ->
            lifecycle.launch { updateNetwork(available) }
        }
        powerSubscription = ports.power.subscribe(
            onSuspend = { lifecycle.launch { willSleep() } },
            onResume = { lifecycle.launch { didWake() } },
        )
        restartTimer()
        loadSavedAccount()
    }

    private fun loadSavedAccount(origin: Preflight = Preflight.RESTORE) {
        val account = settings
        val version = generation.get()
        val commit = commits.get()
        lifecycle.launch {
            val secret = if (account.unsafeBase) null else withContext(io) { SyncCredentials.password(credentials, account) }
            if (!current(version)) return@launch
            // 读取期间保存了没有密码的另一个账号（代数不变）：按当前设置重读（Mac `applyConfiguration` 的 settings 比较）。
            if (account.enabled && !stillSaved(account)) return@launch loadSavedAccount(origin)
            // 未启用的账号也一样：读取期间的保存已按它的设置写好 hasPassword，这次读的是之前的账号。
            if (commits.get() == commit) hasPassword = secret != null
            if (account.enabled) {
                if (account.validationError != null || secret == null) {
                    status = SyncStatus.Failed(tr("同步设置不完整"))
                } else if (origin != Preflight.RESTORE || settingsStore.boolean(SyncSettings.PREFLIGHT_KEY, false)) {
                    beginBackup(account, secret, version, origin)
                } else {
                    configure(account, secret, version)
                }
            }
        }
    }

    /** Can also run on the shutdown-hook thread. No Compose state writes after teardown. */
    @Synchronized
    fun stop() {
        if (closed) return
        closed = true
        generation.incrementAndGet()
        var failure: Exception? = null
        fun release(action: () -> Unit) {
            try {
                action()
            } catch (e: Exception) {
                val previous = failure
                if (previous == null) failure = e else if (previous !== e) previous.addSuppressed(e)
            }
        }
        release { lifecycle.cancel() }
        release { powerSubscription?.close() }
        release { networkSubscription?.close() }
        if (configured) release { database.disableAutomaticSync() }
        powerSubscription = null
        networkSubscription = null
        configured = false
        failure?.let { throw it }
    }

    @Synchronized
    fun syncNow() {
        if (closed) return
        if (configured) {
            request(SyncTrigger.MANUAL)
            return
        }
        val deferred = preflight != null && status == SyncStatus.Idle
        if (!settings.enabled || (!deferred && status !is SyncStatus.Failed)) return
        // 首次备份失败时还没有连接 Core。先重读已保存凭据，再走同一套备份和 404 确认。
        preflight = Preflight.MANUAL
        status = SyncStatus.Idle
        resumeDeferredPreflight()
    }

    /** 睡眠或唤醒等待期内推迟的预检（直接 GET 不经 Core），等待期结束后继续。 */
    private fun resumeDeferredPreflight() {
        val origin = preflight ?: return
        if (closed || status != SyncStatus.Idle || suspended) return
        status = SyncStatus.BackingUp
        loadSavedAccount(origin)
    }

    /** Mac `setForeground`：只转发给 Core。 */
    @Synchronized
    fun setForeground(active: Boolean) {
        if (closed || foreground == active) return
        foreground = active
        if (configured) database.setSyncForeground(active)
    }

    /** Mac `setBackgroundInterval`：保存并重启后台计时器，不影响 Core 的网络状态、唤醒补同步和重试。 */
    @Synchronized
    fun setBackgroundInterval(minutes: Int) {
        if (closed) return
        val updated = settings.copy(backgroundInterval = minutes)
        updated.save(settingsStore)
        settings = updated
        restartTimer()
    }

    /** Settings windows share a controller; serialize saves across the asynchronous credential lookup. */
    suspend fun save(new: SyncSettings, password: String?) = saveLock.withLock {
        if (closed) return@withLock
        val account = normalizedScheme(new)
        // Disabled forms can be incomplete, but never write credentials embedded in an address.
        if (account.unsafeBase) throw SyncSettingsException(tr("服务器地址格式不正确"))
        if (account.enabled) account.validationError?.let { throw SyncSettingsException(it) }
        val secret = withContext(io) {
            if (closed) return@withContext null
            if (!password.isNullOrEmpty() && !SyncCredentials.setPassword(credentials, account, password)) {
                throw SyncSettingsException(tr("无法把密码保存到钥匙串"))
            }
            SyncCredentials.password(credentials, account)
        }
        commitSettings(account, secret)
    }

    @Synchronized
    private fun commitSettings(account: SyncSettings, secret: String?) {
        if (closed) return
        // The interval has its own live control and may have changed while the form was open.
        val updated = account.copy(backgroundInterval = settings.backgroundInterval)
        updated.save(settingsStore, requiresPreflight = updated.enabled)
        settings = updated
        hasPassword = secret != null
        commits.incrementAndGet()
        // Mac 先查密码再 disable()：没有密码时设置已保存为 enabled，但状态和正在运行的配置都不变（spec 07 §2.5、规则 4，A37 a）。
        // 原账号照常同步，它的日志和云端备份引用也留着（Mac 从不清）。
        if (updated.enabled && secret == null) throw SyncSettingsException(tr("请填写应用密码"))
        disable()
        // 真的换了服务器或账号：旧账号的日志和备份引用不再显示（spec 07 §2.5，Windows 规则；临时失败次数已由 disable() 清零）。
        val owner = updated.normalizedURL to updated.username
        if (owner != logAccount) {
            log = emptyList()
            lastBackup = null
            logAccount = owner
        }
        if (updated.enabled && secret != null) beginBackup(updated, secret, generation.get(), Preflight.SAVE)
    }

    /**
     * 读完凭据或备份完成时，已保存的账号还是不是这一个。启用却没填密码的保存（[commitSettings]）不让代数加一，
     * 进行中的备份或读取会在之后回来；Mac 此时的 `applyConfiguration()` 用的是当前设置，不会连上表单之前的账号。
     */
    private fun stillSaved(account: SyncSettings) =
        account.normalizedURL == settings.normalizedURL && account.username == settings.username && settings.enabled

    private fun beginBackup(account: SyncSettings, secret: String, version: Long, origin: Preflight) {
        preflight = origin
        // 直接 GET 不经 Core，睡眠和唤醒等待必须在此处检查。
        if (suspended) {
            status = SyncStatus.Idle
            return
        }
        status = SyncStatus.BackingUp
        backupJob = lifecycle.launch {
            try {
                val result = withContext(io) {
                    val directory = try {
                        Files.createDirectories(cloudBackupDirectory)
                    } catch (_: IOException) {
                        Path.of(System.getProperty("java.io.tmpdir"))
                    }
                    RemoteBackup(account, secret, ports.http, directory, clock).run()
                }
                if (!current(version)) return@launch
                when (result) {
                    is RemoteBackup.Result.Saved -> {
                        lastBackup = result.file
                        configureApproved(account, secret, version, origin)
                    }
                    RemoteBackup.Result.NothingToBackUp -> {
                        if (!stillSaved(account)) {
                            loadSavedAccount(origin)
                        } else {
                            confirmation = Confirmation(account)
                            status = SyncStatus.AwaitingConfirmation
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (current(version)) status = SyncStatus.Failed(SyncErrors.friendly(e.localizedMessage))
            }
        }
    }

    fun confirmCreatingRemoteFile() = confirmCreatingRemoteFile(confirmation)

    @Synchronized
    internal fun confirmCreatingRemoteFile(prompt: Confirmation?) {
        if (!consumeConfirmation(prompt)) return
        val version = generation.get()
        val account = settings
        val origin = preflight ?: return
        preflight = null
        status = SyncStatus.Idle
        lifecycle.launch {
            val secret = withContext(io) { SyncCredentials.password(credentials, account) }
            if (!current(version)) return@launch
            if (secret == null) status = SyncStatus.Failed(tr("同步设置不完整"))
            else configureApproved(account, secret, version, origin)
        }
    }

    @Synchronized
    private fun configureApproved(account: SyncSettings, secret: String, version: Long, origin: Preflight) {
        if (!current(version)) return
        if (!stillSaved(account)) {
            // 备份期间保存了没有密码的另一个账号：照 Mac 按当前设置重读（没有密码 → 同步设置不完整），不连旧账号。
            loadSavedAccount(origin)
            return
        }
        preflight = null
        try {
            settingsStore.remove(SyncSettings.PREFLIGHT_KEY)
            configure(account, secret, version)
            // 前台配置后 Core 会立即同步。后台仅在用户主动重试时补发这次请求，404 确认后也一样。
            if (origin == Preflight.MANUAL && !foreground) request(SyncTrigger.MANUAL)
        } catch (e: IOException) {
            status = SyncStatus.Failed(LocalBackup.describe(e))
        }
    }

    /**
     * A failed save without a password keeps the old running configuration (A37), but a 404
     * only authorizes the checked account. Never apply an old answer to a new endpoint.
     */
    private fun consumeConfirmation(prompt: Confirmation?): Boolean {
        if (closed || prompt == null || prompt !== confirmation || status != SyncStatus.AwaitingConfirmation) return false
        confirmation = null
        if (stillSaved(prompt.account)) return true
        status = SyncStatus.Failed(tr("同步设置不完整"))
        return false
    }

    fun cancelPendingSync() = cancelPendingSync(confirmation)

    @Synchronized
    internal fun cancelPendingSync(prompt: Confirmation?) {
        if (!consumeConfirmation(prompt)) return
        val updated = settings.copy(enabled = false)
        try {
            updated.save(settingsStore, requiresPreflight = false)
        } catch (e: IOException) {
            status = SyncStatus.Failed(LocalBackup.describe(e))
            return
        }
        settings = updated
        disable()
    }

    suspend fun probe(form: SyncSettings, password: String): List<ProbeCheck> {
        // 设置页离开或控制器停止，任一方取消都应中止检测；必要的临时文件清理由 WebDavProbe 负责。
        val check = lifecycle.async(io) {
            val account = normalizedScheme(form)
            if (!account.validDirectory) return@async WebDavProbe(account, "", ports.http).run()
            val secret = password.ifEmpty { SyncCredentials.password(credentials, account).orEmpty() }
            ensureActive()
            WebDavProbe(account, secret, ports.http).run()
        }
        return try { check.await() } finally { check.cancel() }
    }

    private fun normalizedScheme(form: SyncSettings): SyncSettings {
        val url = form.serverURL.trim()
        val end = url.indexOf("://")
        if (end < 0) return form.copy(serverURL = url)
        return form.copy(serverURL = url.take(end).lowercase(Locale.ROOT) + url.substring(end))
    }

    @Synchronized
    private fun configure(account: SyncSettings, password: String, version: Long) {
        if (!current(version)) return
        try {
            val transport = ports.transport(WebDavTransportConfiguration(account.normalizedURL, WebDavCredentials(account.username, password), 15_000))
            attach(transport, version)
        } catch (_: IllegalArgumentException) {
            status = SyncStatus.Failed(tr("服务器地址格式不正确"))
        }
    }

    @Synchronized
    internal fun configureForTesting(transport: SyncBlobTransport) {
        if (closed) return
        disable()
        attach(transport, generation.get())
    }

    private fun attach(transport: SyncBlobTransport, version: Long) {
        // 配置时 Core 就可能启动同步，必须先交代窗口状态和可用性，避免沿用上一个配置。
        database.setSyncForeground(foreground)
        database.setSyncNetworkAvailable(!suspended && ports.network.isAvailable)
        database.configureAutomaticTransportSync(transport) { outcome ->
            lifecycle.launch {
                if (!current(version)) return@launch
                // 回调可能是点「立即同步」之前已排入 EDT 的自动同步，不能直接认领为手动结果。
                val batch = pending
                if (batch == null) record(outcome, false) else batch.received(outcome)
            }
        }
        configured = true
        status = SyncStatus.Idle
    }

    @Synchronized
    private fun disable() {
        generation.incrementAndGet()
        backupJob?.cancel()
        confirmation = null
        retryJob?.cancel()
        preflight = null
        manualAfterWake = false
        transientFailures = 0
        pending = null
        if (configured) database.disableAutomaticSync()
        configured = false
        if (!closed) status = SyncStatus.Disabled
    }

    private fun current(version: Long): Boolean = !closed && generation.get() == version

    /**
     * Core 先将一次实际传输的结果交给配置回调，再将同一实例交给所有等待者。
     * 后台轮询与手动请求可合并，已离线或近期已刷新则只返回给请求方。
     * 用引用一致性区分这些情况，值相等的独立传输仍各记一条。
     */
    private class PendingRequests {
        private val waiting = mutableSetOf<SyncTrigger>()
        private val runs = mutableListOf<WebDavChangeLogSyncOutcome>()
        private var manualRun: WebDavChangeLogSyncOutcome? = null

        fun begin(trigger: SyncTrigger) = waiting.add(trigger)

        fun received(outcome: WebDavChangeLogSyncOutcome) {
            runs.add(outcome)
        }

        fun complete(trigger: SyncTrigger, outcome: WebDavChangeLogSyncOutcome): Boolean {
            waiting.remove(trigger)
            if (runs.any { it === outcome }) {
                if (trigger == SyncTrigger.MANUAL) manualRun = outcome
            } else if (trigger != SyncTrigger.PERIODIC || !outcome.succeeded) {
                // 短路失败按未发起传输处理；近期已刷新导致的周期跳过无需记日志。
                runs.add(outcome)
            }
            return waiting.isEmpty()
        }

        fun publish(record: (WebDavChangeLogSyncOutcome, Boolean) -> Unit) {
            for (run in runs) record(run, run === manualRun)
        }
    }

    @Synchronized
    private fun request(trigger: SyncTrigger) {
        if (closed || !configured) return
        if (suspended) {
            if (trigger == SyncTrigger.MANUAL) manualAfterWake = true
            return
        }
        // 后台计时器、重试和唤醒补同步都只在后台发（Mac 的 `!appActive`），与间隔无关。
        if (trigger == SyncTrigger.PERIODIC && (foreground || pending != null)) return
        val batch = pending ?: PendingRequests().also { pending = it }
        if (!batch.begin(trigger)) return
        if (trigger == SyncTrigger.MANUAL) status = SyncStatus.Syncing
        val version = generation.get()
        // 在第一次挂起前进入 Core 的串行队列，使随后到达的停用/重新配置不可能抢先执行。
        lifecycle.launch(start = CoroutineStart.UNDISPATCHED) {
            val outcome = database.requestSync(trigger)
            // 即使 requestSync 同步返回，也要排在已投递的配置回调之后。
            launch { finishRequest(version, batch, trigger, outcome) }
        }
    }

    private fun finishRequest(version: Long, batch: PendingRequests, trigger: SyncTrigger, outcome: WebDavChangeLogSyncOutcome) {
        if (!current(version) || pending !== batch || !batch.complete(trigger, outcome)) return
        pending = null
        batch.publish(::record)
    }

    private fun record(outcome: WebDavChangeLogSyncOutcome, manual: Boolean) {
        val transient = !outcome.succeeded && SyncErrors.isTransient(outcome.failureMessage)
        transientFailures = if (transient) transientFailures + 1 else 0
        val quiet = transient && transientFailures == 1 && !manual
        val at = clock()
        val message = if (quiet) transientMessage else outcome.failureMessage?.let(SyncErrors::friendly)
        val entry = LogEntry(at, outcome.succeeded, outcome.remoteApplied, message)
        log = listOf(entry) + log.take(LOG_LIMIT - 1)
        // 任意更新的结果都取代上次的重试计划，包括第二次连续失败。
        retryJob?.cancel()
        retryJob = null
        if (outcome.succeeded) {
            status = SyncStatus.Succeeded(at)
        } else if (quiet) {
            if (status == SyncStatus.Syncing) status = SyncStatus.Idle
            if (!foreground) {
                retryJob = lifecycle.launch {
                    delay(transientRetry.toMillis())
                    request(SyncTrigger.PERIODIC)
                }
            }
        } else {
            status = SyncStatus.Failed(message ?: tr("同步失败"))
        }
        if (entry.applied > 0) didApplyRemoteChanges()
    }

    /** Mac `restartBackgroundTimer`：「仅手动」（0）只是不建计时器，已排好的临时错误重试不受影响。 */
    private fun restartTimer() {
        timer?.cancel()
        val minutes = settings.backgroundInterval
        if (!started || minutes <= 0) return
        timer = lifecycle.launch {
            while (isActive) {
                delay(minutes * 60_000L)
                request(SyncTrigger.PERIODIC)
            }
        }
    }

    @Synchronized
    private fun updateNetwork(available: Boolean) {
        if (!closed && configured && !suspended) database.setSyncNetworkAvailable(available)
    }

    @Synchronized
    private fun willSleep() {
        if (closed) return
        suspended = true
        wakeJob?.cancel()
        retryJob?.cancel()
        if (configured) database.setSyncNetworkAvailable(false)
    }

    @Synchronized
    private fun didWake() {
        if (closed) return
        willSleep()
        wakeJob = lifecycle.launch {
            delay(wakeGrace.toMillis())
            suspended = false
            resumeDeferredPreflight()
            updateNetwork(ports.network.isAvailable)
            // 前台的网络恢复由 Core 自行同步；后台补上等待期内跳过的那次（Mac 不看间隔），等待期内点过「立即同步」则按手动请求发。
            val manual = manualAfterWake
            manualAfterWake = false
            if (!foreground) request(if (manual) SyncTrigger.MANUAL else SyncTrigger.PERIODIC)
        }
    }

    companion object {
        const val LOG_LIMIT = 50

        /** 第一次临时错误的说明；日志里等于它的消息用次要色。 */
        val transientMessage: String get() = tr("暂时连不上服务器（可能刚唤醒或网络切换），稍后自动重试")
    }
}
